---
name: longform-spec
description: 撰写通用长文、报告、分析文章、说明文档时使用。覆盖结构骨架、论证纪律、事实核查。用户提到"报告、长文、分析、综述、说明文档、白皮书"等词，或任务不属于公众号/小红书时触发。
---

# 通用长文规范

## 流程

1. **定文体与读者**：报告/分析/说明/观点文，明确读者是谁、读完要能做什么。
2. **出大纲**：写入 `outline.md`（章节骨架 + 每章核心论点一句话）。set_phase(DRAFT)。
3. **成稿**：写入 `draft.md`，遵循硬约束。骨架模板见 `resources/structure-templates.md`。
4. **自查**：read_skill_resource 读 `resources/defect-checklist.md`（含事实核查项），修改后写 `final.md`，set_phase(FINAL)。

## 硬约束

- 先结论后论证：每章开头一段给出该章结论（金字塔原则）。
- 一个论点配至少一个支撑（数据/案例/推理链），孤证不立。
- 区分事实与观点："数据显示"与"我认为"不混用。
- 数字纪律：无把握的数据不写精确值；估算必须标注"估算"及口径。
- 术语一致性：同一概念全篇同一名称，首次出现给定义。
- 长度服从结构：不为凑字数注水，每段有存在理由。

## 细节指针

- 结构骨架模板：`resources/structure-templates.md`
- 交稿前自查（含事实核查）：`resources/defect-checklist.md`