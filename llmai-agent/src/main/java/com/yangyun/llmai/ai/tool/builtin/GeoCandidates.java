package com.yangyun.llmai.ai.tool.builtin;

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
 * 「珠海市(广东)」「珠海(山东青岛)」「茶山(重庆)」「竹海(四川)」「朱海村…」等 10 条结果；
 * 输入 {@code xinyi} 甚至会把「新安(江苏，拼音 xinan)」也带进来。以前天气工具只看
 * 「返回条数是不是 1」，于是任何同名/近似名都只退回一句「以下多个城市 …… 哪一个是你需要的呢？」，
 * 而工具唯一的入参 {@code city} 又是拼音 —— 大模型再怎么换说法都还原不出同一串拼音，
 * 只能反复重发同一个调用，形成结构性死循环（见 docs/troubleshooting/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md）。</p>
 *
 * <p>本类把候选整理成一个<b>有出口、且编号稳定</b>的决策：</p>
 * <ol>
 *   <li><b>同名度分层</b>：拿<b>用户原文里的中文地名</b>（新增的 {@code cityCn} 入参）与候选 {@code name} 比对，
 *       写法一致（信宜）优先，写法不同（新安/信义/新义）直接剔除。
 *       注意不能靠 {@code language=en} 的拉丁名校验：实测同一个 id 1789262 中文名「新安」、
 *       英文名也返回 {@code Xinyi}，比对不出差异；只有中文写法能分出「信宜 ≠ 新安」。</li>
 *   <li><b>排序</b>：同名度 → 人口 → 行政级别 → 地名 id，保证同一关键词每次解析出的顺序完全一致；</li>
 *   <li><b>全局稳定编号</b>：清单里每条打印的编号就是它在排序后候选表里的下标，
 *       所以 {@code seq} 不随「是否带过 admin1」「候选被收窄到几条」而变化
 *       （第一版踩过这个坑：清单里的 1 是信宜、seq=1 却按另一套顺序解析成新安）；</li>
 *   <li><b>是否该问用户</b>：只有和第一名<b>量级相当</b>（同级，或人口差不到 {@link #DOMINANCE_RATIO} 倍）
 *       的候选才算竞争者；没有竞争者就自动锁定，并把「按哪座城查的」写进结果，用户一句话就能纠正。</li>
 * </ol>
 */
public final class GeoCandidates {

    /** 一次最多列几条候选给用户，再多也读不完 */
    public static final int MAX_CHOICES = 5;

    /** 第一名人口是竞争者的多少倍以上就不算歧义（直接锁定第一名） */
    static final int DOMINANCE_RATIO = 5;

    static final int SIGNIFICANT_LEVEL_RANK = 80;

    /** 同名度：候选地名与用户原文写法完全一致（cityCn=信宜 → 信宜） */
    public static final int TIER_EXACT = 0;
    /** 同名度：一方包含另一方，或没传 cityCn（无从判断） */
    public static final int TIER_NEUTRAL = 1;
    /** 同名度：写法明显不同（cityCn=信宜 → 新安/信义/钟山），有更好的候选时剔除 */
    public static final int TIER_DIFFERENT = 2;

    /** 歧义结果的统一开头标记，大模型和日志都靠它判断「这条需要用户选择」 */
    public static final String NEED_CHOICE_FLAG = "【需要用户选择】";

    /** 已锁定结果的统一开头标记 */
    public static final String LOCATED_FLAG = "【查询地点】";

    /** 缺 cityCn 时的开头标记：让模型补一次用户原文的中文地名 */
    public static final String ASK_PARAM_FLAG = "【请补全参数】";

    private GeoCandidates() {
    }

    /** 一条地理编码结果 */
    public record Candidate(String name, String admin1, String admin2, String featureCode,
                            long population, String latitude, String longitude, long id, int nameTier) {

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

        /** 级别中文说明，只用于展示 */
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

        /** 是否和第一名量级相当（值得让用户挑一次） */
        boolean competesWith(Candidate top) {
            long hi = Math.max(top.population(), 0);
            long lo = Math.max(population(), 0);
            if (hi > 0 && lo > 0) {
                // 两个都有人口数据：只看量级，差 DOMINANCE_RATIO 倍以上就不算歧义
                return lo * DOMINANCE_RATIO >= hi;
            }
            if (hi > 0) {
                // 对手连人口数据都没有 → 强者通吃（查「珠海」不必问要不要山东那个村子）
                return false;
            }
            // 都没人口数据：只能比行政级别
            return levelRank() >= SIGNIFICANT_LEVEL_RANK || Math.abs(levelRank() - top.levelRank()) <= 10;
        }

        /** 所属省市（缺了就少展示一段），例如「广东 珠海市」 */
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

        /**
         * 完整地点串：省 市 + 地名，给用户看的正式说法。
         * 省与市即使写法相近也都要留（「吉林 吉林市」＝吉林省吉林市），只在地名与上级重名时不重复
         * （珠海市 → 「广东 珠海市」，信宜 → 「广东 茂名市 信宜」）。
         */
        String fullLocation() {
            List<String> parts = new ArrayList<>();
            for (String upper : new String[]{admin1, admin2}) {
                if (upper != null && !upper.isBlank()) {
                    parts.add(upper.trim());
                }
            }
            boolean nameAlreadyShown = parts.stream()
                    .anyMatch(p -> compactRegion(p).equals(compactRegion(name)));
            if (!nameAlreadyShown && name != null && !name.isBlank()) {
                parts.add(name.trim());
            }
            return parts.isEmpty() ? name : String.join(" ", parts);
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

    /** 带全局稳定编号的候选 */
    public record Numbered(int seq, Candidate candidate) {
    }

    /**
     * 决策结果。
     *
     * @param picked    已确定的城市，非 null 时调用方直接去查天气
     * @param choices    需要用户选择的候选（编号即 {@code seq}，与候选表下标一致，不随参数变化）
     * @param note       补充说明，例如「seq=7 超出范围」
     * @param confident  锁定这个城市有没有实据：与用户写的地名一致、或有人口数据、或用户已选过编号。
     *                   为 false 说明只是按人口/级别硬猜，调用方应当先回去要 {@code cityCn}
     */
    public record Outcome(Candidate picked, List<Numbered> choices, String note, boolean confident) {

        boolean needUserChoice() {
            return picked == null && choices != null && !choices.isEmpty();
        }
    }

    // ==================== 解析与排序 ====================

    /** 把 geocoding 的 results 数组解析成候选（按 cityCn 标注同名度） */
    public static List<Candidate> parse(JsonNode results, String cityCn) {
        List<Candidate> list = new ArrayList<>();
        if (results == null || !results.isArray()) {
            return list;
        }
        for (JsonNode node : results) {
            String name = text(node, "name");
            String latitude = text(node, "latitude");
            String longitude = text(node, "longitude");
            if (name == null || latitude == null || longitude == null) {
                continue;   // 缺经纬度的脏数据没法查天气，直接丢
            }
            long id = node.path("id").asLong(0L);
            list.add(new Candidate(name, text(node, "admin1"), text(node, "admin2"),
                    text(node, "feature_code"), node.path("population").asLong(0L),
                    latitude, longitude, id, nameTier(name, cityCn)));
        }
        return list;
    }

    /**
     * 排序 + 去重（同名同省只留一条），顺序完全确定：同名度 → 人口 → 行政级别 → 地名 id。
     * 只要存在写法一致（或无法判断）的候选，就把「写法明显不同」的那批剔掉。
     *
     * @param cityCn 用户原文里的中文地名（可空；空则不区分同名度）
     */
    public static List<Candidate> ranked(JsonNode results, String cityCn) {
        List<Candidate> parsed = parse(results, cityCn);
        int best = parsed.stream().mapToInt(Candidate::nameTier).min().orElse(TIER_NEUTRAL);
        List<Candidate> kept = best <= TIER_NEUTRAL
                ? parsed.stream().filter(c -> c.nameTier() <= TIER_NEUTRAL).toList()
                : parsed;
        Comparator<Candidate> byScore = Comparator
                .comparingInt(Candidate::nameTier)
                .thenComparing(Comparator.comparingLong(Candidate::population).reversed())
                .thenComparing(Comparator.comparingInt(Candidate::levelRank).reversed())
                .thenComparingLong(Candidate::id);
        Set<String> seen = new LinkedHashSet<>();
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : kept.stream().sorted(byScore).toList()) {
            if (seen.add(c.name() + "#" + c.region())) {
                out.add(c);
            }
        }
        return out;
    }

    /** 没有中文写法可比对时的重载（全部按中性处理） */
    public static List<Candidate> ranked(JsonNode results) {
        return ranked(results, null);
    }

    /** 用户原文地名 vs 候选地名：完全一致 / 相互包含 / 不同 */
    static int nameTier(String candidateName, String cityCn) {
        String a = compactRegion(candidateName);
        String b = compactRegion(cityCn);
        if (a.isEmpty() || b.isEmpty()) {
            return TIER_NEUTRAL;
        }
        if (a.equals(b)) {
            return TIER_EXACT;
        }
        if (a.contains(b) || b.contains(a)) {
            return TIER_NEUTRAL;
        }
        return TIER_DIFFERENT;
    }

    // ==================== 决策 ====================

    /**
     * 决定本次到底查哪座城市。
     *
     * @param ranked  {@link #ranked(JsonNode, String)} 的结果（非空，顺序稳定）
     * @param seq     大模型回传的候选编号（= 候选表下标，1 起）
     * @param admin1  大模型回传的省份/地市名（照抄候选清单里的原文），用于排除同名
     */
    public static Outcome decide(List<Candidate> ranked, Integer seq, String admin1) {
        // 编号永远指全量候选表里的下标，先算出来，后面所有分支共用，保证跨调用一致
        List<Numbered> numbered = numbered(ranked);

        if (seq != null) {
            if (seq < 1 || seq > ranked.size()) {
                return new Outcome(null, head(numbered),
                        "seq=" + seq + " 超出范围（有效编号 1~" + ranked.size() + "）", false);
            }
            // 用户在清单里明确挑过这一条，不需要 cityCn 也算可信
            return new Outcome(ranked.get(seq - 1), null, null, true);
        }

        List<Candidate> pool = ranked;
        String poolNote = null;
        if (admin1 != null && !admin1.isBlank()) {
            String key = compactRegion(admin1);
            List<Candidate> hit = ranked.stream()
                    .filter(c -> regionHaystack(c).contains(key))
                    .toList();
            if (hit.isEmpty()) {
                poolNote = "admin1=" + admin1 + " 没有匹配到候选，已忽略它；请照抄清单里的省份原文或改用 seq 编号";
            } else {
                pool = hit;
            }
        }

        Candidate top = pool.get(0);
        final List<Candidate> searchPool = pool;
        List<Numbered> rivals = numbered.stream()
                .filter(n -> !n.candidate().equals(top)
                        && searchPool.contains(n.candidate())
                        && n.candidate().competesWith(top))
                .limit(MAX_CHOICES - 1L)
                .toList();

        if (pool.size() == 1) {
            return new Outcome(top, null, poolNote, confidentPick(top, poolNote));
        }
        // 没有竞争者时：第一名要么与用户写的地名一致，要么本身有人口数据
        // （如「珠海」：珠海市 220 万 vs 其余全是零人口村子，不该再追问用户）
        if (rivals.isEmpty() && confidentPick(top, poolNote)) {
            String note = poolNote != null ? poolNote
                    : (ranked.size() > 1
                    ? "已按最可能的地点查询，另有 " + (ranked.size() - 1) + " 个同名/近名地点未采用；"
                    + "用户若要的是别处，用 city+seq 或 city+admin1 重查，不要重复调用相同参数" : null);
            return new Outcome(top, null, note, true);
        }
        if (rivals.isEmpty()) {
            // 既没做成拉丁名校验、第一名又没人口数据（一堆小村子）：列几条让用户选，不能静默挑一个
            List<Numbered> fallbackChoices = numbered.stream()
                    .filter(n -> searchPool.contains(n.candidate()))
                    .limit(MAX_CHOICES)
                    .toList();
            return new Outcome(null, new ArrayList<>(fallbackChoices),
                    poolNote != null ? poolNote
                            : "无法确认这些地名与用户写的完全同名（且都是没人口数据的小地名），请让用户确认具体地点",
                    false);
        }
        List<Numbered> choices = new ArrayList<>();
        choices.add(numbered.get(ranked.indexOf(top)));
        choices.addAll(rivals);
        return new Outcome(null, choices, poolNote, false);
    }

    /** 锁定第一名有没有实据（详见 {@link Outcome#confident()}） */
    private static boolean confidentPick(Candidate top, String poolNote) {
        return top.nameTier() == TIER_EXACT || top.population() > 0 || poolNote != null;
    }

    // ==================== 文案 ====================

    /** 需要用户选择时的返回文本：稳定编号 + 明确的「下一步只能怎么做」 */
    public static String askUserText(String city, List<Numbered> choices, String note) {
        StringBuilder sb = new StringBuilder();
        sb.append(NEED_CHOICE_FLAG).append(" city=").append(city).append(" 匹配到 ").append(choices.size())
                .append(" 个量级相当的地方，无法自行确定（行首数字就是 seq 的值，可能不连续，请原样使用）：\n");
        for (Numbered n : choices) {
            sb.append(n.seq()).append(". ").append(n.candidate().describe())
                    .append("（seq=").append(n.seq()).append("）\n");
        }
        if (note != null && !note.isBlank()) {
            sb.append("提示：").append(note).append('\n');
        }
        sb.append("本轮请这样处理（禁止用完全相同的参数重复调用本工具）：\n")
                .append("1) 把上面的候选原样列给用户（每行的省市归属和 seq 都要保留，别只写地名），")
                .append("请他回复编号，然后直接结束本轮回答。\n")
                .append("2) 用户选定后，再调 queryWeather(city=\"").append(city)
                .append("\", seq=用户选的那一行括号里的 seq)；seq 不会因为带了 admin1 或换个参数而改变。\n")
                .append("用完全相同的参数重复调用只会得到同样的清单，属于无效操作。");
        return sb.toString();
    }

    /**
     * 模型漏传 {@code cityCn} 时的返回文本：先要一次用户原文的中文地名，
     * 同时也把候选（含 seq）摆出来，保证模型就算不去补参数也能直接问用户，不会卡住。
     */
    public static String askParamText(String city, List<Numbered> choices) {
        List<Numbered> shown = head(choices);
        StringBuilder sb = new StringBuilder();
        sb.append(ASK_PARAM_FLAG).append("city=").append(city).append(" 没带 cityCn，而候选有 ").append(shown.size())
                .append(" 个写法不同的地方，只按人口/级别猜不可靠（历史上就猜错过一次）：\n");
        for (Numbered n : shown) {
            sb.append(n.seq()).append(". ").append(n.candidate().describe()).append("（seq=").append(n.seq()).append("）\n");
        }
        sb.append("请这样处理（二选一，都不许用完全相同的参数重发）：\n")
                .append("A) 用户原文里有中文地名的话，照抄进 cityCn 立刻重调一次：")
                .append("queryWeather(city=\"").append(city).append("\", cityCn=\"用户写的地名\")，例：信宜、珠海；\n")
                .append("B) 用户只给了拼音/英文、没有中文写法，就把上面的候选列给用户请他回复编号，然后结束本轮回答。");
        return sb.toString();
    }

    /**
     * 确定城市后附在天气结果前的两行：先说清「查的是哪个具体地点」，再硬性要求模型把这个地点写进回答。
     *
     * <p>为什么要单独写一行要求：日志里模型只回「**信宜今天天气**」，用户无从判断系统查的是不是他要的
     * 那个信宜（事故 2 里它查成了江苏徐州新安）。工具知道完整归属（广东 茂名市），就必须让模型说出来。</p>
     *
     * @param userWrote 用户/模型传入的地名写法（{@code cityCn}，没有就用拼音），用于对比提醒
     * @param note      补充说明（例如「另有 9 个同名/近名地点未采用」），可为 null
     */
    public static String locatedText(Candidate c, String userWrote, String note) {
        StringBuilder sb = new StringBuilder();
        sb.append(LOCATED_FLAG).append(c.fullLocation()).append('（').append(c.levelLabel());
        if (c.population() > 0) {
            sb.append("｜人口").append(c.population());
        }
        sb.append("）\n");
        String wrote = userWrote == null || userWrote.isBlank() ? "用户写的地名" : userWrote.trim();
        sb.append("【回答要求】回答开头必须写明完整地点「").append(c.fullLocation())
                .append("」，不能只复述用户输入的「").append(wrote)
                .append("」，否则用户无法确认查的是哪一处");
        if (note != null && !note.isBlank()) {
            sb.append("；").append(note);
        }
        sb.append("。若这不是用户要的地方，用户说一声就用 city+seq 或 city+admin1 重查，不要重复调用相同参数。");
        return sb.append('\n').toString();
    }

    // ==================== 内部 ====================

    /** 给候选表打上从 1 开始的稳定编号（展示与 seq 解析共用） */
    public static List<Numbered> numbered(List<Candidate> ranked) {
        List<Numbered> out = new ArrayList<>(ranked.size());
        for (int i = 0; i < ranked.size(); i++) {
            out.add(new Numbered(i + 1, ranked.get(i)));
        }
        return out;
    }

    private static List<Numbered> head(List<Numbered> numbered) {
        return numbered.size() <= MAX_CHOICES ? numbered : numbered.subList(0, MAX_CHOICES);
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

    /** 拼音/地名比对用的归一化：只留字母数字，「Xin'an」→「xinan」，「广东 汕尾市」→「广东汕尾」 */
    public static String normalizeKey(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (char ch : raw.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(ch)) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /** 去掉「省/市/自治区/特别行政区」等后缀再比对，方便「广东」与「广东省」等价 */
    static String compactRegion(String raw) {
        return normalizeRegion(raw).replace(" ", "");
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
