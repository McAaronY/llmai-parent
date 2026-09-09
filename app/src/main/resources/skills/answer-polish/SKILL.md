---
name: answer-polish
description: 中文回答排版规范：结论先行、分点陈述、代码与数据用结构化块。当用户要求"整理/总结/写成报告/排版好看一点"时使用。
license: Apache-2.0
metadata:
  version: 1.0.0
  agents: chatAgent
allowed-tools: read_skill_file
---

# 使用步骤

1. 先按 `references/style-guide.md` 的结构确定要哪一类模板（问答 / 对比 / 报告）；
2. 输出时遵守三条硬规则：
   - 第一句给结论，不写"让我来帮你分析"这类开场白；
   - 超过 3 个要点必须用列表，每点不超过 2 行；
   - 数字、字段名、代码用反引号包裹，表格数据用 Markdown 表格；
3. 用户没有指定长度时，正文控制在 300 字以内，末尾补一句"需要展开哪部分可以继续问"。
