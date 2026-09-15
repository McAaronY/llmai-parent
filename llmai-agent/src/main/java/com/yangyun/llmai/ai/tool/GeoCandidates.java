package com.yangyun.llmai.ai.tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 地理编码候选归一。
 *
 * <p>open-meteo 的 geocoding 接口是<b>模糊匹配</b>：输入拼音 {@code zhuhai} 会一次返回
 * 「珠海市(广东)」「珠海(山东青岛)」「茶山(重庆)」「竹海(四川)」「朱海村…」等 10 条结果。
 * 以前天气工具只看「返回条数是不是 1」，于是任何同名/近似名都会退回一句
 * 「以下多个城市 …… 哪一个是你需要的呢？」，而工具唯一的入参 {@code city} 又是拼音，
 * 大模型再怎么换说法都还原不出同一串拼音 —— 只能反复用同一参数重调，形成结构性死循环。</p>
 *
 * <p>本类把候选整理成一个<b>有出口的</b>决策，配合 {@code seq}/{@code admin1} 两个新入参，
 * 让「多个候选」能真正落到唯一城市上：</p>
 * <ol>
 *   <li><b>排序</b>：行政级别高者优先，同级别看人口，都相同看地名 id（保证编号稳定，下一轮重算也一致）；</li>
 *   <li><b>显著性</b>：地级市及以上（或人口 ≥ 10 万）才算「真正的歧义候选」，
 *       同名/近名的村庄、模糊匹配出来的不相关地名直接丢弃，避免把噪声摆到用户面前；</li>
 *   <li><b>决策</b>：显著候选只有 1 个 → 自动采用（并在结果里说明按哪座城市查的）；
 *       ≥ 2 个 → 返回带编号的候选清单，让大模型本轮就把选项转述给用户，用户选定后用
 *       {@code seq}/{@code admin1} 再查一次。</li>
 * </ol>
 */
public final class GeoCandidates {

    /** 候选清单最多列几条，再多大模型也转述不完 */
    public static final int MAX_CHOICES = 5;

    /** 人口达到这个量级就认为是「值得让用户选」的地方 */
    static final long SIGNIFICANT_POPULATION = 100_000L;

    /** 行政级别达到这个档位（地级市及以上）就认为是「值得让用户选」的地方 */
    static final int SIGNIFICANT_LEVEL_RANK = 80;

    /** 歧义结果的统一开头标记，大模型和日志都靠它判断「这条需要用户选择」 */
    public static final String NEED_CHOICE_FLAG = "【需要用户选择】";

    private GeoCandidates() {
    }

    /** 一条地理编码结果 */
    public record Candidate(String name, String admin1, String admin2, String featureCode,
                            long population, String latitude, String longitude, long id) {

        /** open-meteo feature_code → 档位分，越大越「像个城市」 */
        int levelRank() {
            return switch (featureCode == null ? "" : featureCode.toUpperCase(Locale.ROOT)) {
                case "PPLC" -> 100;   // 国家首都
                case "PPLA", "ADM1" -> 90;  // 省/州首府
                case "PPLA2", "ADM2" -> 80; // 地级市
                case "PPLA3", "ADM3" -> 70; // 县城
                case "PPLA4" -> 60;   // 乡镇
                case "PPLH" -> 40;    // 历史聚落
                case "PPL" -> 20;     // 普通居民点
                default -> 10;
            };
        }

        /** 级别中文说明，只用于给用户看 */
        String levelLabel() {
            return switch (featureCode == null ? "" : featureCode.toUpperCase(Locale.ROOT)) {
                case "PPLC" -> "首都";
                case "PPLA", "ADM1" -> "省会";
                case "PPLA2", "ADM2" -> "地级市";
                case "PPLA3", "ADM3" -> "县城";
                case "PPLA4" -> "乡镇";
                case "PPLH" -> "历史聚落";
                case "PPL" -> "居民点";
                default -> "地名";
            };
        }

        /** 是否算「真正的歧义候选」：县级以上或人口够多 */
        boolean significant() {
            return levelRank() >= SIGNIFICANT_LEVEL_RANK || population >= SIGNIFICANT_POPULATION;
        }

        /** 所属省市（少了就少展示一段），例如「广东 珠海市」 */
        String region() {
            List<String> parts = new ArrayList<>();
            if (admin1 != null && !admin1.isBlank()) {
                parts.add(admin1);
            }
            if (admin2 != null && !admin2.isBlank() && !admin2.equals(admin1)) {
                parts.add(admin2);
            }
            return String.join(" ", parts);
        }

        /** 一行候选说明：珠海市（广东 珠海市｜地级市｜人口2207090） */
        String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(name).append('（').append(region().isEmpty() ? "未知归属" : region());
            sb.append('｜').append(levelLabel());
            if (population > 0) {
                sb.append("｜人口").append(population);
            }
            return sb.append('）').toString();
        }
    }

    /**
     * 决策结果。
     *
     * @param picked  已经确定的城市，非 null 时调用方直接去查天气
     * @param choices 需要用户选择的候选清单（已带稳定编号，seq 就是它在清单里的序号）
     * @param note    给用户/大模型的补充说明，例如「seq=7 超出范围」
     */
    public record Outcome(Candidate picked, List<Candidate> choices, String note) {

        boolean needUserChoice() {
            return picked == null && choices != null && !choices.isEmpty();
        }
    }

    // ==================== 解析与排序 ====================

    /** 把 geocoding 的 results 数组解析成候选，跳过缺经纬度的脏数据 */
    public static List<Candidate> parse(JsonNode results) {
        List<Candidate> list = new ArrayList<>();
        if (results == null || !results.isArray()) {
            return list;
        }
        for (JsonNode node : results) {
            String name = text(node, "name");
            String latitude = text(node, "latitude");
            String longitude = text(node, "longitude");
            if (name == null || latitude == null || longitude == null) {
                continue;
            }
            list.add(new Candidate(name, text(node, "admin1"), text(node, "admin2"),
                    text(node, "feature_code"), node.path("population").asLong(0L),
                    latitude, longitude, node.path("id").asLong(0L)));
        }
        return list;
    }

    /** 排序 + 去重（同名同省只留一条），保持确定性：级别 → 人口 → 地名 id */
    public static List<Candidate> ranked(JsonNode results) {
        Comparator<Candidate> byScore = Comparator
                .comparingInt((Candidate c) -> -c.levelRank())
                .thenComparing(Comparator.comparingLong(Candidate::population).reversed())
                .thenComparingLong(Candidate::id);
        Set<String> seen = new LinkedHashSet<>();
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : parse(results).stream().sorted(byScore).toList()) {
            if (seen.add(c.name() + "#" + c.region())) {
                out.add(c);
            }
        }
        return out;
    }

    /** 值得摆到用户面前的候选（最多 {@link #MAX_CHOICES} 条） */
    public static List<Candidate> significantOf(List<Candidate> ranked) {
        List<Candidate> out = ranked.stream().filter(Candidate::significant).limit(MAX_CHOICES).toList();
        return new ArrayList<>(out);
    }

    // ==================== 决策 ====================

    /**
     * 决定本次到底查哪座城市。
     *
     * @param ranked  {@link #ranked(JsonNode)} 的结果（非空）
     * @param seq     大模型回传的候选编号（用户在候选清单里选的第几个，1 起）
     * @param admin1  大模型回传的省份/地市名（照抄候选清单里的原文），用于排除同名
     */
    public static Outcome decide(List<Candidate> ranked, Integer seq, String admin1) {
        List<Candidate> choices = significantOf(ranked);

        if (seq != null) {
            // 编号取自已排序的显著候选清单；清单为空时退回全量候选，保证用户看得见的那个序号能用
            List<Candidate> pool = pickPool(choices, ranked);
            if (seq < 1 || seq > pool.size()) {
                if (pool.size() == 1) {
                    // 用户选了个不存在的编号，但其实只剩一个候选：直接用掉，比再问一轮好
                    return new Outcome(pool.getFirst(), null,
                            "seq=" + seq + " 超出范围（只有 1 个候选），已按它查询");
                }
                return new Outcome(null, pool, "seq=" + seq + " 超出范围（有效编号 1~" + pool.size() + "）");
            }
            return new Outcome(pool.get(seq - 1), null, null);
        }

        if (admin1 != null && !admin1.isBlank()) {
            String key = compactRegion(admin1);
            List<Candidate> hit = ranked.stream()
                    .filter(c -> regionHaystack(c).contains(key))
                    .limit(MAX_CHOICES)
                    .toList();
            if (hit.size() == 1) {
                return new Outcome(hit.getFirst(), null, null);
            }
            if (hit.isEmpty()) {
                List<Candidate> pool = pickPool(choices, ranked);
                if (pool.size() <= 1) {
                    return new Outcome(pool.getFirst(), null,
                            "admin1=" + admin1 + " 没匹配上，已按最相关的一个地点查询（可让用户换说法后用 seq 重查）");
                }
                return new Outcome(null, pool,
                        "admin1=" + admin1 + " 没有匹配到任何候选，请照抄候选清单里的省份原文（如「广东」），或改用 seq 编号");
            }
            return new Outcome(null, new ArrayList<>(hit),
                    "admin1=" + admin1 + " 仍对应 " + hit.size() + " 个地方，请让用户进一步确认");
        }

        // 没给消歧参数：按候选强弱自动判定
        if (choices.size() == 1) {
            return new Outcome(choices.getFirst(), null, null);
        }
        if (choices.size() >= 2) {
            return new Outcome(null, choices, null);
        }
        // 全是乡镇/村庄级小地名：按地理编码相关度取第一条，至少比反复追问有用
        return new Outcome(ranked.getFirst(), null, "同名候选都不超过县级，已按最相关的一条查询");
    }

    // ==================== 文案 ====================

    /** 需要用户选择时的返回文本：编号清单 + 明确的「下一步只能怎么做」 */
    public static String askUserText(String city, List<Candidate> choices, String note) {
        StringBuilder sb = new StringBuilder();
        sb.append(NEED_CHOICE_FLAG).append(" city=").append(city).append(" 匹配到 ").append(choices.size())
                .append(" 个地方，无法自行确定：\n");
        for (int i = 0; i < choices.size(); i++) {
            sb.append(i + 1).append(". ").append(choices.get(i).describe()).append('\n');
        }
        if (note != null && !note.isBlank()) {
            sb.append("提示：").append(note).append('\n');
        }
        sb.append("本轮请这样处理（禁止用完全相同的参数重复调用本工具）：\n")
                .append("1) 把上面的候选用中文列给用户，请他回复编号；然后直接结束本轮回答。\n")
                .append("2) 用户选定后，再调 queryWeather(city=\"").append(city)
                .append("\", seq=编号) 或 queryWeather(city=\"").append(city)
                .append("\", admin1=\"候选里的省份原文\") 就能拿到天气。\n")
                .append("用完全相同的参数重复调用只会得到同样的清单，属于无效操作。");
        return sb.toString();
    }

    /**
     * 确定城市后附加在天气结果前的一行，让大模型知道「按哪儿查的」，答用户可以顺带说明，说错了也能纠正。
     *
     * @param note 补充说明（例如「另有 4 个近名地点未采用」），由调用方决定要不要给
     */
    public static String locatedText(Candidate c, String note) {
        StringBuilder sb = new StringBuilder();
        sb.append("【查询地点】").append(c.name());
        if (!c.region().isEmpty()) {
            sb.append('（').append(c.region()).append('｜').append(c.levelLabel());
            if (c.population() > 0) {
                sb.append("｜人口").append(c.population());
            }
            sb.append('）');
        }
        if (note != null && !note.isBlank()) {
            sb.append('（').append(note).append('）');
        }
        return sb.append('\n').toString();
    }

    /** 唯一命中/自动选定时的补充说明：只在真的存在近名噪声时才需要 */
    public static String autoPickNote(List<Candidate> ranked, Candidate picked) {
        long others = ranked.stream()
                .filter(c -> !c.equals(picked))
                .count();
        if (others <= 0) {
            return null;
        }
        return "已按最可能的地点查询，另有 " + others + " 个同名/近名地点未采用；用户若要的是别处，"
                + "用 city+seq 或 city+admin1 重查，不要重复调用相同参数";
    }

    /** 把候选的名称/省/市拼成一串去后缀的文本，方便「广东」/「广东 汕尾市」/「汕尾」都能匹配 */
    private static String regionHaystack(Candidate c) {
        StringBuilder sb = new StringBuilder();
        for (String s : new String[]{c.name(), c.admin1(), c.admin2()}) {
            if (s != null) {
                sb.append(s);
            }
        }
        return compactRegion(sb.toString());
    }

    /** 去后缀再去空格，方便比较「广东」/「广东省」/「广东 汕尾市」 */
    static String compactRegion(String raw) {
        return normalizeRegion(raw).replace(" ", "");
    }

    /** 取候选池：优先用显著候选清单，空了就退回全量候选（截断到 MAX_CHOICES） */
    private static List<Candidate> pickPool(List<Candidate> choices, List<Candidate> ranked) {
        if (!choices.isEmpty()) {
            return choices;
        }
        return ranked.size() <= MAX_CHOICES ? ranked : ranked.subList(0, MAX_CHOICES);
    }

    /** 去掉「省/市/自治区/特别行政区」等后缀并转小写，方便比较「广东」与「广东省」 */
    static String normalizeRegion(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        for (String suffix : List.of("特别行政区", "自治区", "自治州", "地区", "省", "市", "县", "区", "盟")) {
            if (s.endsWith(suffix) && s.length() > suffix.length()) {
                s = s.substring(0, s.length() - suffix.length());
                break;
            }
        }
        return s;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asText();
        return s == null || s.isBlank() ? null : s;
    }
}
