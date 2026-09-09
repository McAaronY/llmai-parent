---
name: stock-brief
description: A 股个股一页纸速览。当用户要某只股票的"简报/速览/基本面/看下这只票"时使用；需要先取行情数据再按模板组织。
license: Apache-2.0
metadata:
  version: 1.0.0
  agents: financeAgent
allowed-tools: read_skill_file
---

# 使用步骤

1. 用行情工具取最新价、涨跌幅、成交额、市盈率（工具名以本次可用工具为准，形如
   `fuyao-a-share__get_stock_quote`）；
2. 严格按 `references/template.md` 的小节顺序输出，不增不减小节；
3. 任何工具没返回的字段写"暂无数据"，**禁止**用记忆或推测填充；
4. 末尾固定加一行："以上为公开数据整理，不构成投资建议。"

# 注意

- 用户只给股票名称时，先确认代码（如"贵州茅台"→ 600519），拿不准就问；
- 涉及基金/指数的问题不用本技能，用对应的行情工具直接回答。
