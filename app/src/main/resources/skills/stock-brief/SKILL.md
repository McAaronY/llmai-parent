---
name: stock-brief
description: A 股个股一页纸速览。当用户要某只股票的"简报/速览/基本面/看下这只票/走势图/K线图"时使用；需要先取行情数据再按模板组织，并支持生成 ECharts 图表展示走势。
license: Apache-2.0
metadata:
  version: 2.2.0
  agents: financeAgent
allowed-tools:
  - read_skill_file
  - fuyao-a-share__get_a_share_prices_historical
  - fuyao-a-share__get_a_share_prices_snapshot
  - fuyao-a-share__get_a_share_financials_indicators
  - fuyao-a-share__get_a_share_valuations_snapshot
  - fuyao-meta__get_meta_tickers_search
  - generateEcharts
---

# 使用步骤

## 1. 确认股票代码
- 用户只给股票名称时，先确认代码（如"贵州茅台"→ 600519.SH），拿不准就问；
- 必须使用同花顺代码格式：6 位数字 + `.SH`/`.SZ`/`.BJ`（如 `600519.SH`、`000001.SZ`）。

## 2. 获取核心行情数据（并行调用，提高效率）
- **实时快照**：`fuyao-a-share__get_a_share_prices_snapshot`（最新价、涨跌幅、成交额、换手率等）
- **历史 K 线**：`fuyao-a-share__get_a_share_prices_historical`（按需获取日线/周线/月线，用于绘图）
- **财务指标**：`fuyao-a-share__get_a_share_financials_indicators`（PE、PB、ROE、净利率等）
- **估值快照**：`fuyao-a-share__get_a_share_valuations_snapshot`（市盈率、市净率、股息率等）
- **代码搜索**：`fuyao-meta__get_meta_tickers_search`（用户只给名称时用）

## 3. 生成 ECharts K 线图（核心新增）
**必须调用 `generateEcharts` 后端工具生成图表**，而非直接调用 `fe_Echarts`。

**调用参数（K线图）**：
```json
{
  "chartType": "kline",
  "title": "平安银行(000001.SZ) K线图",
  "data": "<fuyao-a-share__get_a_share_prices_historical 返回的 data.item JSON 字符串>",
  "options": {
    "interval": "1d",
    "adjust": "forward",
    "maPeriods": [5, 10, 20, 60],
    "days": 120
  }
}
```

**工具返回**：完整的 ECharts option JSON 字符串，**直接传给 `fe_Echarts` 前端工具渲染**。

**图表生成规则**：
1. **K 线图（主图）**：必须包含
   - 日/周/月 K 线（开高低收）
   - MA5、MA10、MA20、MA60 均线（可通过 maPeriods 自定义）
   - 成交量副图（红涨绿跌）
   - 数据区域缩放（滑块+内部缩放）
2. **时间范围**：默认近 120 个交易日（约 6 个月），用户可指定
3. **复权方式**：默认前复权（`adjust: "forward"`），可指定不复权/后复权
4. **K 线周期**：支持日线(1d)、周线(1w)、月线(1mo)

## 4. 组装输出（文本 + 图表）
严格按 `references/template.md` 的小节顺序输出，在相应位置嵌入图表：
- **快照表格**下方：嵌入 K 线主图（`generateEcharts` 返回的 option JSON → `fe_Echarts` 渲染）
- **技术分析**小节：如需 MACD/BOLL 等指标图，另行调用 `generateEcharts`（后续扩展）
- 任何工具没返回的字段写"暂无数据"，**禁止**用记忆或推测填充

## 5. 末尾固定声明
"以上为公开数据整理，不构成投资建议。"

# 注意

- 涉及基金/指数的问题不用本技能，用对应的行情工具直接回答。
- **数据流向**：MCP 历史行情工具 → `generateEcharts`（后端计算均线、生成 option JSON） → `fe_Echarts`（前端渲染）
- 避免 LLM 手工拼装 ECharts option，减少 token 消耗与出错率